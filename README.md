# G1 Companion

G1 Companion is an Android-based connection hub and utility app for the Even Realities G1 smart glasses. Built entirely in Kotlin using Coroutines, it manages complex Bluetooth Low Energy (BLE) communications to stream data directly to the user's heads-up display (HUD).

Currently, the primary feature is **Real-Time Subtitles**. By leveraging WebRTC Voice Activity Detection (VAD), the app intelligently captures speech, translates it using OpenAI's Whisper and GPT models, and renders the text onto the glasses in a natural, chronological feed.

### ✨ Key Features
*   **Live AI Translation:** Captures microphone audio and streams context-aware, translated subtitles to the G1 display with low latency.
*   **Smooth HUD Rendering:** Features a custom display manager that buffers and dynamically scrolls text line-by-line to prevent eye strain and UI flickering.
*   **Smart Audio Capture:** Integrates WebRTC VAD to filter out background noise, ensuring only active speech is sent for processing.
*   **Direct BLE Integration:** Includes a robust packet protocol implementation for communicating with the G1 hardware, keeping the display alive with background heartbeats, and reading device states (e.g., battery levels and TouchBar triggers).
*   **Modular Architecture:** Designed to be easily expanded with new features like custom routing, notifications, or AI interactions.

### 🛠 Tech Stack
*   **Language:** Kotlin
*   **Asynchrony:** Kotlin Coroutines & Flows
*   **Bluetooth:** Nordic Semiconductor Android BLE Library
*   **Audio Processing:** WebRTC VAD (Voice Activity Detection)
*   **AI Integrations:** OpenAI API (GPT-4o-mini & Whisper)