# G1 Translation HUD - Development Context

This document captures the architecture, linguistic logic, and hardware-specific nuances implemented for the G1 Assistant project. Use this as primary context for future development turns.

## 1. Core Architecture: The "Single Source of Truth"
To prevent text disappearing or flickering during the hand-off from live transcription to final translation, we use a **Unified Phrase Model**.

- **Service:** `TranslateService` manages a `MutableStateFlow<List<TranslatedPhrase>>`.
- **Model:** `TranslatedPhrase` contains `originalText`, `translatedText`, `confidence`, and an `id`.
- **Atomic Updates:** A phrase starts as a "Translating..." placeholder in the list. When the AI finishes, the list is updated **in-place** by matching the phrase `id`.
- **UI Hand-off:** In `G1ViewModel`, we ensure the History list is updated *before* the live buffer is cleared, creating a zero-gap transition.

## 2. Linguistic Logic: Stabilized 3-Segment Splitter
For languages like Thai (which lack standard spaces) and for general conversational stability, we use a "Lagged Buffer" logic.

- **Trigger:** We wait until the live transcript contains **3 distinct segments** (delimited by spaces or punctuation).
- **Commit:** We split off the **first 2 segments** for translation.
- **Remainder (The Stabilizer):** The **3rd segment** remains in the "Live" buffer on the phone.
- **Benefit:** This ensures that Whisper has "settled" on the text before it is sent to the AI, reducing incorrect translations and single-word summaries caused by mid-sentence changes.
- **Hard Punctuation:** `[ . ? ! ]` always triggers an immediate commit of everything in the buffer.

## 3. G1 Hardware (HUD) Handling: `G1DisplayManager`
The G1 glasses have specific display constraints and stability requirements.

- **Scrolling HUD:** The display follows a natural scrolling model (4 lines max). New text is appended to the bottom, shifting old text up.
- **Smart Merging:** If a new piece of text fits within **32 characters** on the *current* last line, it is merged horizontally rather than jumping to a new line.
- **Reading Time:** Display time is calculated as `600ms base + 25ms per character`.
- **Auto-Clear:** The HUD automatically clears after **10 seconds** of silence.
- **Stability:** A minimum **600ms delay** is enforced between Bluetooth updates to ensure G1 stability.

## 4. AI & API Configuration
- **Model Selection:** Supports hot-swapping between `gpt-realtime-2.1-mini` (default) and older models.
- **Optimized Latency:** `output_modalities` is set to `["text"]` only (audio generation disabled).
- **Turn Detection:** `silence_duration_ms` is set to **350ms** for snappy responses.
- **Translation Prompt:** Instructed to be **Literal & Fluent**. Supports a `correction` field in JSON to retroactively fix the *previous* phrase if new context changes the meaning.

## 5. UI Layout
- **Live Translation:** Primary screen for real-time HUD control. Default source: **Thai**.
- **Mic Loopback:** Hardware monitor for G1 stem microphones.
- **Settings:** Configuration for models and hardware overrides.
- **Auto-Scroll:** The phone UI automatically animates to the latest translation.

## 6. Core Hardware Integration (G1 SDK)
The `com.example.fahrplan.core` package handles the low-level BLE communication.

- **Dual-Stem Management:** The `G1` class manages two separate `G1Device` instances (Left and Right stems). Both must be connected for full functionality.
- **Connection Logic:** Scans for devices starting with `DEVICE_NAME_PREFIX`. Connection requires pairing both stems simultaneously via `awaitAll`.
- **PCM Audio Stream:** Streams 16-bit, 24kHz Mono PCM audio from the right stem microphone.
- **Packet Protocol:** Uses specialized packets for requests:
    - `SendTextPacket`: Sends text to the OLED displays.
    - `MicRequestPacket`: Controls the hardware microphone state.
    - `ExitRequestPacket`: Clears the display and returns to the home screen.
- **Interaction:** Exposes `quickNoteEvents` (Flow<Boolean>) for hardware button presses (TouchBar).

---
*Created on: 2026-08-22*
