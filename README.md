# G1 Companion

**G1 Companion** is a high-performance Android companion application and real-time translation & HUD intelligence hub built specifically for the **Even Realities G1 Smart Glasses**. Engineered for ultra-low latency, real-time speech translation, live teleprompter transcription, advanced audio DSP, and deep hardware telemetry, it seamlessly links local on-device AI inference and cloud models with custom heads-up display (HUD) rendering engines.

---

## 🌟 Key Features

### 🎙️ Real-Time Translation (`Live Translation`)
* **Continuous Streaming Translation:** Captures speech and translates continuously across **40+ global languages**.
* **Flexible Audio Input Sources:** Stream audio directly from the **Phone Microphone** or directly from the **G1 Glasses Microphones** over Bluetooth LE.
* **Hybrid AI Engine:**
  * **Cloud Streaming:** OpenAI Realtime WebSocket API (`gpt-realtime-2.1-mini`, `gpt-realtime-1.5`) & GPT translation models (`gpt-4o-mini`, `gpt-4o`).
  * **On-Device Offline AI:** Fully offline local **Whisper** speech recognition (ONNX Runtime / C++) and Meta **NLLB-200** ONNX neural translation models.
  * **Android Native Speech Engine:** Fallback to device-native Android speech-to-text recognition.
* **Language ID & Hallucination Suppression:** Integrates **Google ML Kit Language Identification** to detect and filter out translation hallucinations (such as blocking unintended English output when translating non-English audio).
* **Live Audio Visualizer:** Real-time audio waveform and amplitude display during active streaming sessions.

### 📝 Live Teleprompter Transcription (`Live Transcription`)
* **Dedicated Speech-to-Text Mode:** Real-time streaming transcription focused on instant speech recognition without translation.
* **Teleprompter HUD Streaming:** Streams live transcripts line-by-line directly to the G1 display.
* **Source Selection:** Toggle between Phone mic and G1 Glasses mic on the fly.

### 💬 Text Translation (`Text Translation`)
* **On-Demand Text Lookup:** Quick manual text-to-text translation interface powered by on-device local NLLB neural models.

### 👓 Dual-Engine G1 Display Manager (`G1DisplayManager`)
* **Native HUD Text Page (0x4E):** Renders Latin scripts (English, German, French, Spanish, Italian, etc.) using native 4-line teleprompter line-by-line scrolling.
* **1-Bit Bitmap Canvas Engine (`G1BitmapRenderer`):** Dynamically formats, wraps, and renders complex or non-Latin scripts (Thai, Chinese, Japanese, Korean, Arabic, Cyrillic, Hindi, Hebrew, etc.) into crisp **1-bit monochrome graphics** on the fly for 100% font compatibility on G1 displays.
* **Force Bitmap Mode:** Optional toggle to render all languages via the bitmap engine for custom graphic presentation.
* **Smart Keep-Alive & Battery Management:** Animated visual dots indicate mic activity during silence, while automatically clearing and dimming the display when inactive to maximize G1 glasses battery life.

### 🧩 Real-Time Transcript Stabilization (`TranscriptProcessor`)
* **Smart Speech Chunking:** Strategy-based chunkers (`StandardChunkingStrategy`, `ThaiChunkingStrategy`, `EnglishChunkingStrategy`) stabilize fast-flowing speech output.
* **Visual Jitter Elimination:** Prevents teleprompter line-flickering, word duplication, and text jumps on the heads-up display.
* **Debounce & Silence Controls:** Configurable debounce delay and VAD silence frame thresholds.

### 🎛️ Multi-Layer Audio DSP & Noise Reduction Pipeline
* **Neural Noise Suppression:**
  * **RNNoise:** C++ JNI RNN-based noise suppression for real-time background noise isolation.
  * **DeepFilterNet v3:** Deep learning speech enhancement powered by ONNX Runtime at 48kHz.
* **Audio Filtering & Gain:**
  * **Software High-Pass Filter:** Butterworth filter cutting sub-100Hz rumble, wind noise, and low-frequency hum.
  * **Software Digital Gain Multiplier:** Adjustable audio gain control (0x – 200x) for low-volume environments.
  * **Hardware NS & AGC Toggles:** Direct control over Android system Hardware Noise Suppression and Auto Gain Control.
* **VAD & Sound Classification:**
  * **WebRTC VAD:** Low-latency frame voice activity detection.
  * **Cloud Silence Suppressor & Local Voice Segmenter:** Dual-stage silence boundary management.
  * **YAMNet Sound Classifier:** TensorFlow Lite audio classification model filtering out background non-speech noise (coughing, laughter, ambient noise).

### 🎙️ Voice Notes Recorder (`Voice Notes`)
* **High-Quality Audio Clips:** Record, store, and playback voice notes captured from either Phone or G1 Glasses microphones.
* **Interactive Audio Player:** Full playback controls with scrub bar, duration formatting, file renaming, and deletion.
* **Hardware Quick-Note Trigger:** Hardware gesture integration allowing quick voice recording triggers from the glasses.

### ⚙️ Hardware Controls & Telemetry (`Device Settings`)
* **Display Position & Depth:** Fine-tune display vertical height (0–8) and visual depth (1–9) with live HUD preview support.
* **Brightness Management:** Adjust manual brightness levels (0–42) or toggle Auto-Brightness with real-time hardware state fetching.
* **Head-Up Posture Activation:** Set head-up activation trigger angle (0–60°) and calibrate natural posture resting state.
* **HUD Notification Center:** Push test notifications to glasses with configurable auto-display settings and display timeouts (1–255 sec).

### 📥 Built-in Model Downloader (`Model Downloader`)
* **On-Demand Model Management:** Download and manage required local ONNX models directly within the app:
  * Meta NLLB-200 Translation ONNX models (`encoder`, `decoder`, `embed_and_lm_head`, `cache_initializer`).
  * Whisper ONNX Speech Recognition models (INT8 Quantized & Thai fine-tuned variants).
* **Download Controls:** Real-time download progress tracking, file size formatting, and one-tap local storage deletion.

### 📊 Event Monitor & BLE Telemetry (`Event Monitor`)
* **Live Gesture & Event Log:** Real-time log monitor for G1 BLE events including TouchBar single, double, and triple tap gestures, head-lift states, Even AI mode triggers, dashboard open/close signals, and battery status.

---

## 🛠️ Tech Stack & Architecture

* **Architecture:** Kotlin, Coroutines, StateFlow / SharedFlow, Android Jetpack Compose (Material 3), Navigation Compose, MVVM + Repository pattern.
* **BLE & Hardware Protocol:** Nordic Semiconductor BLE SDK (`nordic.ble.ktx`, `nordic.scanner`), custom G1 framing protocol (Native 0x4E text page, 1-bit BMP canvas engine, Even AI audio streaming, hardware notifications, brightness & posture control).
* **On-Device AI Inference:** Microsoft ONNX Runtime Android (`onnxruntime-android`, `onnxruntime-extensions-android`), TensorFlow Lite Task Audio (`tensorflow-lite-task-audio`), Google ML Kit Language ID (`language-id`).
* **Cloud AI Endpoints:** OpenAI Realtime WebSocket API & REST API (`OkHttp`).
* **Audio & DSP:** C++ JNI (CMake), RNNoise, WebRTC VAD (`android-vad`), DeepFilterNet v3, YAMNet, Butterworth High-Pass Filter.

---

## 🚀 Getting Started

### Prerequisites
1. **Android Studio:** Ladybug (2024.2) or newer.
2. **Android Device:** Running Android 9.0 (API level 28) or higher with Bluetooth & Location enabled.
3. **Hardware:** Even Realities G1 Smart Glasses.

### Setup
1. Clone the repository:
   ```bash
   git clone https://github.com/your-username/g1-android.git
   cd g1-android
   ```
2. Open the project in Android Studio.
3. (Optional) Configure `OPENAI_API_KEY` in `local.properties` for OpenAI cloud fallback:
   ```properties
   OPENAI_API_KEY=your_api_key_here
   ```
4. Build and deploy the `:app` module to your Android device.

---

## 📱 Application Screens & Navigation

* 🏠 **Home Screen:** BLE connection status tile, quick launcher grid for all features, and glasses telemetry.
* 🌐 **Live Translation Screen:** Real-time speech-to-text translation across 40+ languages, audio source selector (Phone/Glasses), engine picker, live visualizer waveform, and HUD streaming.
* 🗣️ **Live Transcription Screen:** Dedicated live teleprompter speech recognition mode without translation.
* 🔤 **Text Translation Screen:** Quick text-to-text translation using local NLLB ONNX models.
* 🎙️ **Voice Notes Screen:** Record, manage, and play back audio clips captured from Phone or G1 mics with interactive player controls.
* 🕶️ **Device Settings Screen:** Fine-tune G1 display height/depth, manual/auto brightness, head-up posture angle calibration, and send test notifications.
* 🎛️ **Settings Screen:** Configure audio gain, toggle RNNoise / DeepFilterNet noise suppression, high-pass filter, VAD sensitivity, force-bitmap HUD mode, API keys, and model preferences.
* 📥 **Model Downloader Screen:** View, download, or delete local Whisper and NLLB ONNX models for offline operation.
* 📡 **Event Monitor Screen:** Live telemetry terminal logging BLE gestures, head lifts, dashboard events, and battery level updates.

---

## 📄 License

This project is licensed under the MIT License - see the LICENSE file for details.
